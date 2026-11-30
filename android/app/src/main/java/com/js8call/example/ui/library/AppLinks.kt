package com.js8call.example.ui.library

import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.NavHostFragment
import com.google.android.material.navigation.NavigationBarView
import com.js8call.example.R

/** Buttons in guides that open part of the app: `[[app:target|Label]]`. */
object AppLinks {
    private val TARGETS = mapOf(
        "traffic" to R.id.navigation_traffic,
        "team" to R.id.navigation_team,
        "map" to R.id.navigation_map,
        "prop" to R.id.navigation_map,
        "nets" to R.id.navigation_nets,
        "radio" to R.id.navigation_monitor,
        "digest" to R.id.navigation_digest,
        "settings" to R.id.navigation_settings,
        "library" to R.id.navigation_library,
        "reports" to R.id.navigation_reports
    )

    /** Not a tab: opens the Sync clock from GPS dialog. */
    private const val GPS_TIME = "gps-time"

    fun known(target: String) = target in TARGETS || target == GPS_TIME

    /** Switch tab if it is on the bar/rail, else navigate to it. */
    fun open(f: Fragment, target: String) {
        if (target == GPS_TIME) {
            com.js8call.example.ui.GpsTimeSyncDialog.show(f.childFragmentManager)
            return
        }
        val dest = TARGETS[target] ?: return
        // Propagation is a view on the Map tab now.
        if (target == "prop") {
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(f.requireContext()).edit()
                .putString(com.js8call.example.ui.map.MapHostFragment.PREF_MODE, com.js8call.example.ui.map.MapHostFragment.PROP).apply()
        }
        if (target == "map") {
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(f.requireContext()).edit()
                .putString(
                    com.js8call.example.ui.map.MapHostFragment.PREF_MODE,
                    com.js8call.example.ui.map.MapHostFragment.STATIONS
                ).apply()
        }
        val nav = NavHostFragment.findNavController(f)
        val bar = f.requireActivity().findViewById<NavigationBarView>(R.id.bottom_navigation)
        if (bar?.menu?.findItem(dest) != null) {
            bar.selectedItemId = dest
            // A tab reopens where it was left (perhaps on another guide); a link to it means the tab itself.
            if (nav.currentDestination?.id != dest) nav.popBackStack(dest, false)
        } else {
            nav.navigate(dest)
        }
    }

    fun openGuide(f: Fragment, guideId: String) {
        NavHostFragment.findNavController(f).navigate(R.id.navigation_guide, bundleOf(GuideFragment.ARG_ID to guideId))
    }
}
