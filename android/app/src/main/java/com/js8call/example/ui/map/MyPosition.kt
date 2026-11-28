package com.js8call.example.ui.map

import android.content.Context
import androidx.preference.PreferenceManager
import com.js8call.example.reports.Geo
import com.js8call.example.reports.LatLon

/**
 * This station's position on the map, and for range, bearing and propagation: the centre of the
 * grid square in Settings, at the precision the operator chose, and never the phone's GPS fix.
 * A 4-character grid puts the dot in the middle of a ~100 km square, so the operator controls what
 * the map (and any screenshot of it) shows; GPS is only read when they tap "Update grid from GPS location" in Settings,
 * and only what they keep in the grid field is used.
 */
fun myPosition(ctx: Context): LatLon? {
    val grid = PreferenceManager.getDefaultSharedPreferences(ctx).getString("grid", "").orEmpty()
    return Geo.maidenheadToLatLon(grid)
}
