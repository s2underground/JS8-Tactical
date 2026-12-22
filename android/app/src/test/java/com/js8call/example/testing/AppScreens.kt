package com.js8call.example.testing

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.util.quietly
import org.robolectric.Shadows.shadowOf

/** Opens screens inside the real app under Robolectric and finds things in them. */
object AppScreens {
    /** Runs [block] with the app open. Returns nothing, so it can be a JUnit test's whole body. */
    fun withApp(block: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { block(it) }
    }

    fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Process-wide singletons keep the Application of the test that made them; Robolectric gives
     * every test a new one. Drop them so each test starts clean.
     */
    fun resetSingletons() {
        for (cls in listOf(
            com.js8call.example.ui.traffic.TrafficViewModel::class.java,
            com.js8call.example.ui.TransmitViewModel::class.java,
            com.js8call.example.storeforward.HeldStore::class.java,
            com.js8call.example.reports.ReportStore::class.java,
            com.js8call.example.nets.NetStore::class.java
        )) {
            quietly { cls.getDeclaredField("instance").apply { isAccessible = true }.set(null, null) }
        }
    }

    /** Keeps the main looper turning until [done] (for work handed to a background thread), up to [ms]. */
    fun idleUntil(ms: Long = 10_000, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            idle()
            if (done()) return true
            Thread.sleep(20)
        }
        return false
    }

    fun host(a: MainActivity) = a.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment

    /** Navigates to [dest] and returns the screen's fragment once it has drawn. */
    fun open(s: ActivityScenario<MainActivity>, dest: Int, args: Bundle? = null): Fragment {
        s.onActivity { host(it).navController.navigate(dest, args) }
        idle()
        var f: Fragment? = null
        s.onActivity { f = host(it).childFragmentManager.primaryNavigationFragment }
        return checkNotNull(f) { "no screen for $dest" }
    }

    fun currentDestination(s: ActivityScenario<MainActivity>): Int? {
        var id: Int? = null
        s.onActivity { id = host(it).navController.currentDestination?.id }
        return id
    }

    /** Every view under [root], depth first. */
    fun all(root: View): List<View> = buildList {
        fun walk(v: View) {
            add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
    }

    inline fun <reified T : View> find(root: View): List<T> = all(root).filterIsInstance<T>()

    fun texts(root: View): List<String> = find<TextView>(root).map { it.text.toString() }

    fun hasText(root: View, part: String) = texts(root).any { part in it }

    /** The dialog shown last. */
    fun dialog(): androidx.appcompat.app.AlertDialog =
        org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog

    /** Taps choice [which] in a single- or multi-choice dialog. */
    fun choose(d: androidx.appcompat.app.AlertDialog, which: Int) {
        val list = d.listView
        list.performItemClick(list.adapter.getView(which, null, list), which, list.adapter.getItemId(which))
        idle()
    }

    /** Taps a dialog button: [android.content.DialogInterface.BUTTON_POSITIVE] and so on. */
    fun press(d: androidx.appcompat.app.AlertDialog, button: Int) {
        d.getButton(button).performClick()
        idle()
    }
}
