package com.js8call.example

import com.js8call.example.dashboard.DashboardController
import com.js8call.example.screenshot.ScreenshotMode
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticSettingsTest {

    @Test fun secretsAreNeverReported() {
        for (key in listOf(DashboardController.KEY_PIN, ScreenshotMode.PREF_KEY, "restart_receiver_token")) {
            assertFalse(key, DiagnosticSettings.reportable(key))
        }
    }

    @Test fun identifyingSettingsAreNeverReported() {
        val identifying =
            listOf("callsign", "grid", "my_info", "my_status", "my_groups", "team_roster", "atak_host", "rigctld_host", "atak_sent_uids")
        for (key in identifying) {
            assertFalse(key, DiagnosticSettings.reportable(key))
        }
    }

    @Test fun aSettingNobodyListedStaysOut() {
        assertFalse(DiagnosticSettings.reportable("some_new_setting"))
        assertTrue("a secret-looking name stays out even if listed by mistake", DiagnosticSettings.NEVER.containsMatchIn("relay_api_key"))
    }

    @Test fun everyListedSettingPassesTheSecondCheck() {
        val blocked = DiagnosticSettings.ALLOWED.filter { DiagnosticSettings.NEVER.containsMatchIn(it) }
        assertTrue("listed but blocked by NEVER (take them off the list): $blocked", blocked.isEmpty())
        assertTrue(DiagnosticSettings.reportable(DashboardController.KEY_PIN_ENABLED))
        assertTrue(DiagnosticSettings.reportable("ai_download_whisper-base"))
    }

    /**
     * Every setting on the Settings screen has been decided: shown in reports, or kept out on
     * purpose (listed here). A new setting fails this test until someone picks one.
     */
    @Test fun everySettingOnTheSettingsScreenIsDecided() {
        val keptOut = setOf(
            // Identify the operator, their team or where they are
            "callsign", "grid", "my_info", "my_status", "my_groups", "traffic_auto_show_groups", "map_licence_grids",
            "atak_host", "rigctld_host",
            // Secrets
            DashboardController.KEY_PIN,
            // Buttons, headings and read-only rows: they store nothing
            "about_licences", "app_version", "notification_settings", "atak_help", "atak_legend", "atak_remove", "atak_test",
            "custom_frequencies_manage", "radio_profiles_manage", "dashboard_address", "dashboard_category",
            "hamlib_usb_category", "cm108_category", "qmx_category", "heartbeat_category",
            "diagnostics_last_error", "diagnostics_share", "history_clear", "hb_offset", "open_ai", "open_library",
            "screenshot_mode_new_aliases", "time_sync_wwv"
        )
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val xml = File(res, "xml/preferences.xml").readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        val keys = Regex("app:key=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }.toSet()
        assertTrue("no keys found in preferences.xml", keys.size > 50)
        val undecided = keys.filter { !DiagnosticSettings.reportable(it) && it !in keptOut }
        assertTrue("add each to DiagnosticSettings.ALLOWED or to keptOut here: $undecided", undecided.isEmpty())
        val both = keys.filter { DiagnosticSettings.reportable(it) && it in keptOut }
        assertTrue("both reported and kept out: $both", both.isEmpty())
    }
}
