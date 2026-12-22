package com.js8call.example.dashboard

/** The files that make up the dashboard page (assets/dashboard), and the paths they are served at. */
object DashboardAssets {
    /**
     * The map's outlines are the one large file and never change with the traffic, so a browser keeps
     * them for a day rather than fetching them over the mesh on every visit.
     */
    private const val OUTLINES_MAX_AGE_S = 86_400

    /** Every file, read with [read] (file name to bytes). */
    fun load(read: (String) -> ByteArray): Map<String, DashboardHttp.Asset> = mapOf(
        "/" to DashboardHttp.Asset("text/html; charset=utf-8", read("index.html")),
        "/app.js" to DashboardHttp.Asset("text/javascript; charset=utf-8", read("app.js")),
        "/map.js" to DashboardHttp.Asset("text/javascript; charset=utf-8", read("map.js")),
        "/style.css" to DashboardHttp.Asset("text/css; charset=utf-8", read("style.css")),
        "/map.json" to DashboardHttp.Asset("application/json; charset=utf-8", read("map.json"), OUTLINES_MAX_AGE_S)
    )
}
