package com.js8call.example.ui

import android.os.Looper
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.util.argBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every screen in the app opens, lays out and draws its first state without crashing. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class ScreensSmokeTest(@Suppress("unused") private val name: String, private val dest: Int, private val callsign: String?) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens(): List<Array<Any?>> = listOf(
            arrayOf("traffic", R.id.navigation_traffic, null),
            arrayOf("map", R.id.navigation_map, null),
            arrayOf("nets", R.id.navigation_nets, null),
            arrayOf("propagation", R.id.navigation_propagation, null),
            arrayOf("library", R.id.navigation_library, null),
            arrayOf("guide", R.id.navigation_guide, null),
            arrayOf("team", R.id.navigation_team, null),
            arrayOf("digest", R.id.navigation_digest, null),
            arrayOf("reports", R.id.navigation_reports, null),
            arrayOf("report editor", R.id.navigation_report_edit, null),
            arrayOf("ai", R.id.navigation_ai, null),
            arrayOf("net", R.id.navigation_net, null),
            arrayOf("monitor", R.id.navigation_monitor, null),
            arrayOf("messages", R.id.navigation_messages, null),
            arrayOf("everything", R.id.navigation_everything, null),
            arrayOf("conversation", R.id.navigation_conversation, "K1ABC"),
            arrayOf("settings", R.id.navigation_settings, null)
        )
    }

    @Test fun opens() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a -> host(a).navController.navigate(dest, callsign?.let { argBundle("callsign", it) }) }
            shadowOf(Looper.getMainLooper()).idle()
            s.onActivity { a ->
                val host = host(a)
                assertEquals(dest, host.navController.currentDestination?.id)
                val screen = host.childFragmentManager.primaryNavigationFragment
                assertNotNull("no fragment", screen)
                assertNotNull("no view", screen!!.view)
            }
        }
    }

    private fun host(a: MainActivity) = a.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
}
