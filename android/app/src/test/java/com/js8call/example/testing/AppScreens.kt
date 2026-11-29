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
import org.robolectric.Shadows.shadowOf

/** Opens screens inside the real app under Robolectric and finds things in them. */
object AppScreens {
    fun <T> withApp(block: (ActivityScenario<MainActivity>) -> T): T =
        ActivityScenario.launch(MainActivity::class.java).use { block(it) }

    fun idle() = shadowOf(Looper.getMainLooper()).idle()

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
}
