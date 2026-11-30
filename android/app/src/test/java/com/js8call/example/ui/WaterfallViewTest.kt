package com.js8call.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.R
import com.js8call.example.service.TxOffsets
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/**
 * The waterfall: a tap or drag moves the TX offset (with a prompt outside most radios' passband),
 * and each marker state draws. Drawn a handful of times only: Robolectric's stand-in canvas keeps
 * a text record of every draw.
 */
@RunWith(RobolectricTestRunner::class)
class WaterfallViewTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var view: WaterfallView
    private lateinit var renderer: WaterfallRenderer
    private val offsets = mutableListOf<Float>()

    @Before fun setUp() {
        view = WaterfallView(ContextThemeWrapper(app, R.style.Theme_JS8Call))
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 1000, 200)
        renderer = WaterfallRenderer()
        view.bindRenderer(renderer)
        view.onOffsetChanged = { offsets += it }
    }

    @After fun tearDown() {
        renderer.release()
    }

    /** One line of spectrum, so the view knows its scale (about 3,000 Hz across). */
    private fun spectrum() {
        renderer.updateSpectrum(FloatArray(512) { -90f + (it % 7) }, 46.875f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
    }

    private fun drawOnce() {
        val bmp = Bitmap.createBitmap(1000, 200, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
    }

    private fun touch(action: Int, x: Float) {
        val t = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(t, t, action, x, 100f, 0)
        assertTrue(view.onTouchEvent(e))
        e.recycle()
    }

    @Test fun withoutSpectrumItIsBlackAndTapsDoNothing() {
        view.bindRenderer(null)
        drawOnce()
        touch(MotionEvent.ACTION_UP, 500f)
        assertTrue(offsets.isEmpty())
    }

    @Test fun aTapMovesTheTxOffset() {
        spectrum()
        touch(MotionEvent.ACTION_DOWN, 400f)
        touch(MotionEvent.ACTION_MOVE, 450f)
        touch(MotionEvent.ACTION_UP, 500f)
        assertEquals(1, offsets.size)
        assertTrue("${offsets.single()}", offsets.single() in 1000f..2500f)
        assertEquals(offsets.single(), view.txOffsetHz)
        assertNull("inside the passband: no prompt", ShadowToast.getLatestToast())
        touch(MotionEvent.ACTION_DOWN, 500f)
        touch(MotionEvent.ACTION_CANCEL, 500f)
        assertEquals("a cancelled drag changes nothing", 1, offsets.size)
    }

    @Test fun anOffsetOutsideMostRadiosPassbandGetsAPromptNotALimit() {
        spectrum()
        touch(MotionEvent.ACTION_UP, 10f)
        assertTrue(ShadowToast.getTextOfLatestToast().contains("below what most radios pass"))
        touch(MotionEvent.ACTION_UP, 995f)
        assertTrue(ShadowToast.getTextOfLatestToast().contains("above what most radios pass"))
        assertEquals("both kept", 2, offsets.size)
        assertTrue(view.txOffsetHz > 2700f)
    }

    @Test fun everyMarkerDraws() {
        spectrum()
        TxOffsets.setHeartbeat(app, TxOffsets.HB_ZONE)
        view.txArtifactsHz = listOf(1980f)
        view.heardBackHz = 1510f
        drawOnce()
        view.onAirBandwidthHz = 50f
        view.onAirHz = view.txOffsetHz // sending on the TX offset
        drawOnce()
        view.onAirHz = TxOffsets.nextHeartbeat(app) // sending a heartbeat
        drawOnce()
        view.onAirHz = 2300f // somewhere else
        drawOnce()
        TxOffsets.setHeartbeat(app, TxOffsets.HB_TX)
        view.onAirHz = null
        drawOnce()
        view.clear()
    }
}
